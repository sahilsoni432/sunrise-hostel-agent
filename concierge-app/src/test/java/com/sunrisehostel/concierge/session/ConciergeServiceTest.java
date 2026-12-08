package com.sunrisehostel.concierge.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.sunrisehostel.concierge.agent.AgentLoop;
import com.sunrisehostel.concierge.agent.GuestContext;
import com.sunrisehostel.concierge.config.AgentProperties;
import com.sunrisehostel.concierge.config.McpServerProperties;
import com.sunrisehostel.concierge.llm.ChatMessage;
import com.sunrisehostel.concierge.llm.ChatModel;
import com.sunrisehostel.concierge.llm.LlmResponse;
import com.sunrisehostel.concierge.llm.ToolCall;
import com.sunrisehostel.concierge.llm.ToolDefinition;
import com.sunrisehostel.concierge.mcp.ToolGateway;
import com.sunrisehostel.concierge.mcp.ToolResult;
import com.sunrisehostel.concierge.trace.TraceEvent;
import com.sunrisehostel.concierge.agent.SystemPromptFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

class ConciergeServiceTest {

    private static final String GUESTS_JSON =
            "[{\"id\":\"G1\",\"name\":\"Aarav Sharma\",\"room\":305}]";

    @TempDir
    Path temporaryDirectory;

    @Test
    void startsOnlyKnownGuestsWithSystemPrompt() throws IOException {
        ConciergeService service = service(new FakeChatModel(), properties(6, 1000, List.of()), fixedClock());

        assertThatThrownBy(() -> service.start("unknown")).isInstanceOf(UnknownGuestException.class);
        ConciergeSession session = service.start("G1");

        assertThat(session.guestContext()).isEqualTo(new GuestContext("G1", 305));
        assertThat(session.history()).hasSize(1);
        assertThat(session.history().get(0).role()).isEqualTo("system");
        assertThat(session.history().get(0).content()).contains("Sunrise Hostel");
    }

    @Test
    void sendsPreviousUserMessageAndReplyInFollowingModelCall() throws IOException {
        FakeChatModel model = new FakeChatModel(
                () -> response("First reply"),
                () -> response("Second reply"));
        ConciergeService service = service(model, properties(6, 1000, List.of()), fixedClock());
        ConciergeSession session = service.start("G1");

        service.chat(session, "first message");
        service.chat(session, "second message");

        assertThat(model.receivedMessages.get(1))
                .contains(ChatMessage.user("first message"))
                .contains(ChatMessage.assistant("First reply", List.of()));
    }

    @Test
    void includesNormalizedTurnEventsInChatResult() throws IOException {
        ConciergeService service = service(
                new FakeChatModel(() -> response("Hello guest!")),
                properties(6, 1000, List.of()),
                fixedClock());
        ConciergeSession session = service.start("G1");

        ChatResult result = service.chat(session, "Hello\u00A0there");

        assertThat(result.trace()).extracting(TraceEvent::type)
                .containsExactly("user_message", "model_call", "final_reply");
        assertThat(result.trace().get(0).turn()).isEqualTo(1);
        assertThat(result.trace().get(0).data()).containsEntry("text", "Hello there");
        assertThat(result.trace().get(2).data())
                .containsEntry("text", "Hello guest!")
                .containsEntry("awaitingApproval", false);
    }

    @Test
    void doesNotCallModelWhileApprovalIsPending() throws IOException {
        FakeChatModel model = new FakeChatModel(() -> response(null, approvalCall("approval-call")));
        ConciergeService service = service(
                model,
                properties(6, 1000, List.of("booking_request_checkout")),
                fixedClock());
        ConciergeSession session = service.start("G1");

        ChatResult pending = service.chat(session, "check out tomorrow");
        ChatResult blocked = service.chat(session, "another request");

        assertThat(model.calls).isEqualTo(1);
        assertThat(blocked.reply()).isEqualTo("Please approve or reject the pending action first.");
        assertThat(blocked.pendingApproval()).isSameAs(pending.pendingApproval());
        assertThat(pending.trace().get(pending.trace().size() - 1).data())
                .containsEntry("awaitingApproval", true)
                .doesNotContainKey("text");
        assertThat(blocked.trace().get(blocked.trace().size() - 1).data())
                .containsEntry("awaitingApproval", true)
                .doesNotContainKey("text");
    }

    @Test
    void approvalMustMatchAndCanOnlyBeDecidedOnce() throws IOException {
        FakeChatModel model = new FakeChatModel(
                () -> response(null, approvalCall("approval-call")),
                () -> response("Approved"));
        FakeToolGateway gateway = new FakeToolGateway();
        ConciergeService service = service(
                model,
                gateway,
                properties(6, 1000, List.of("booking_request_checkout")),
                fixedClock());
        ConciergeSession session = service.start("G1");
        ChatResult pending = service.chat(session, "check out tomorrow");

        assertThatThrownBy(() -> service.decide(session, "wrong-id", true))
                .isInstanceOf(ApprovalNotFoundException.class);
        assertThat(service.decide(session, pending.pendingApproval().approvalId(), true).reply())
                .isEqualTo("Approved");
        assertThat(gateway.calls).isEqualTo(1);
        assertThatThrownBy(() -> service.decide(session, pending.pendingApproval().approvalId(), true))
                .isInstanceOf(ApprovalNotFoundException.class);
    }

    @Test
    void rejectsBlankAndTooLongMessages() throws IOException {
        ConciergeService service = service(new FakeChatModel(), properties(6, 4, List.of()), fixedClock());
        ConciergeSession session = service.start("G1");

        assertThatThrownBy(() -> service.chat(session, " \t"))
                .isInstanceOf(InvalidMessageException.class)
                .hasMessage("Please type a message of up to 4 characters.");
        assertThatThrownBy(() -> service.chat(session, "12345"))
                .isInstanceOf(InvalidMessageException.class)
                .hasMessage("Please type a message of up to 4 characters.");
    }

    @Test
    void trimsWholeTurnsAndKeepsToolRepliesWithTheirCalls() throws IOException {
        List<Supplier<LlmResponse>> responses = new ArrayList<>();
        for (int turn = 0; turn < 10; turn++) {
            String callId = "lookup-" + turn;
            responses.add(() -> response(null, new ToolCall(callId, "booking_get_mine", "{}")));
            responses.add(() -> response("reply-" + callId));
        }
        ConciergeService service = service(
                new FakeChatModel(responses),
                properties(6, 1000, List.of()),
                fixedClock());
        ConciergeSession session = service.start("G1");

        for (int turn = 0; turn < 10; turn++) {
            service.chat(session, "request " + turn);
        }

        List<ChatMessage> history = session.history();
        assertThat(history).hasSizeLessThanOrEqualTo(7);
        assertThat(history.get(1).role()).isEqualTo("user");
        for (int index = 0; index < history.size(); index++) {
            ChatMessage message = history.get(index);
            if ("tool".equals(message.role())) {
                assertThat(history.subList(0, index).stream()
                        .filter(earlier -> "assistant".equals(earlier.role()))
                        .flatMap(earlier -> earlier.toolCalls().stream())
                        .map(ToolCall::id))
                        .contains(message.toolCallId());
            }
        }
    }

    @Test
    void refreshesPromptWhenDateChanges() throws IOException {
        MutableClock clock = new MutableClock(
                Instant.parse("2026-12-02T18:05:00Z"),
                ZoneId.of("Asia/Kolkata"));
        ConciergeService service = service(new FakeChatModel(
                () -> response("First"),
                () -> response("Second")), properties(6, 1000, List.of()), clock);
        ConciergeSession session = service.start("G1");
        String firstPrompt = session.history().get(0).content();

        clock.advance(Duration.ofDays(1));
        service.chat(session, "next day");

        assertThat(firstPrompt).contains("Wednesday 2 December 2026");
        assertThat(session.history().get(0).content()).contains("Thursday 3 December 2026");
    }

    @Test
    void normalizesReplyWithoutChangingStoredAssistantMessage() throws IOException {
        String rawReply = "A\u00A0B\u2007C\u202FD\u2010E\u2011F";
        ConciergeService service = service(
                new FakeChatModel(() -> response(rawReply)),
                properties(6, 1000, List.of()),
                fixedClock());
        ConciergeSession session = service.start("G1");

        ChatResult result = service.chat(session, "normalize");

        assertThat(result.reply()).isEqualTo("A B C D-E-F");
        assertThat(session.history().get(session.history().size() - 1).content()).isEqualTo(rawReply);
    }

    private ConciergeService service(
            FakeChatModel model,
            AgentProperties properties,
            Clock clock) throws IOException {
        return service(model, new FakeToolGateway(), properties, clock);
    }

    private ConciergeService service(
            FakeChatModel model,
            FakeToolGateway gateway,
            AgentProperties properties,
            Clock clock) throws IOException {
        Path guestFile = Files.writeString(temporaryDirectory.resolve("guests.json"), GUESTS_JSON);
        JsonMapper jsonMapper = JsonMapper.builder().build();
        GuestDirectory directory = new GuestDirectory(
                new McpServerProperties(null, guestFile.toString(), null),
                jsonMapper);
        AgentLoop loop = new AgentLoop(model, gateway, properties, jsonMapper);
        return new ConciergeService(directory, new SystemPromptFactory(clock), loop, properties, clock, jsonMapper);
    }

    private static AgentProperties properties(int maxMessages, int maxLength, List<String> approvalTools) {
        return new AgentProperties(
                6,
                0.1,
                800,
                new AgentProperties.Approval(approvalTools),
                new AgentProperties.Memory(maxMessages),
                maxLength,
                new AgentProperties.Trace(false, "traces"));
    }

    private static Clock fixedClock() {
        return Clock.fixed(Instant.parse("2026-12-02T18:05:00Z"), ZoneId.of("Asia/Kolkata"));
    }

    private static ToolCall approvalCall(String callId) {
        return new ToolCall(
                callId,
                "booking_request_checkout",
                "{\"requested_time\":\"2026-12-05T07:00:00\"}");
    }

    private static LlmResponse response(String content, ToolCall... calls) {
        return new LlmResponse(content, List.of(calls), null, null);
    }

    private static final class FakeChatModel implements ChatModel {

        private final List<Supplier<LlmResponse>> responses;
        private final List<List<ChatMessage>> receivedMessages = new ArrayList<>();
        private int calls;

        @SafeVarargs
        private FakeChatModel(Supplier<LlmResponse>... responses) {
            this(List.of(responses));
        }

        private FakeChatModel(List<Supplier<LlmResponse>> responses) {
            this.responses = responses;
        }

        @Override
        public LlmResponse complete(List<ChatMessage> messages, List<ToolDefinition> tools) {
            calls++;
            receivedMessages.add(List.copyOf(messages));
            return responses.get(Math.min(calls - 1, responses.size() - 1)).get();
        }
    }

    private static final class FakeToolGateway implements ToolGateway {

        private int calls;

        @Override
        public List<ToolDefinition> tools() {
            return List.of();
        }

        @Override
        public ToolResult call(String toolName, Map<String, Object> arguments, GuestContext context) {
            calls++;
            return new ToolResult("Booking details", false);
        }
    }

    private static final class MutableClock extends Clock {

        private Instant instant;
        private final ZoneId zone;

        private MutableClock(Instant instant, ZoneId zone) {
            this.instant = instant;
            this.zone = zone;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
