package com.sunrisehostel.concierge.session;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.sunrisehostel.concierge.agent.AgentLoop;
import com.sunrisehostel.concierge.agent.AgentTurn;
import com.sunrisehostel.concierge.agent.PendingApproval;
import com.sunrisehostel.concierge.agent.SystemPromptFactory;
import com.sunrisehostel.concierge.config.AgentProperties;
import com.sunrisehostel.concierge.llm.ChatMessage;
import com.sunrisehostel.concierge.trace.SessionTrace;
import com.sunrisehostel.concierge.trace.TraceEvent;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.stereotype.Service;

@Service
public class ConciergeService {

    private static final String PENDING_APPROVAL_REPLY = "Please approve or reject the pending action first.";

    private final GuestDirectory guestDirectory;
    private final SystemPromptFactory systemPromptFactory;
    private final AgentLoop agentLoop;
    private final AgentProperties agentProperties;
    private final Clock clock;
    private final JsonMapper jsonMapper;

    public ConciergeService(
            GuestDirectory guestDirectory,
            SystemPromptFactory systemPromptFactory,
            AgentLoop agentLoop,
            AgentProperties agentProperties,
            Clock clock,
            JsonMapper jsonMapper) {
        this.guestDirectory = guestDirectory;
        this.systemPromptFactory = systemPromptFactory;
        this.agentLoop = agentLoop;
        this.agentProperties = agentProperties;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper");
    }

    public ConciergeSession start(String guestId) {
        var guestContext = guestDirectory.contextFor(guestId)
                .orElseThrow(() -> new UnknownGuestException(guestId));
        SessionTrace trace = new SessionTrace(guestId, clock, jsonMapper, agentProperties.trace());
        return new ConciergeSession(guestContext, systemPromptFactory.build(), trace);
    }

    public ChatResult chat(ConciergeSession session, String message) {
        Objects.requireNonNull(session, "session");
        synchronized (session) {
            if (message == null || message.isBlank() || message.length() > agentProperties.maxMessageLength()) {
                throw new InvalidMessageException(
                        "Please type a message of up to " + agentProperties.maxMessageLength() + " characters.");
            }
            SessionTrace trace = session.trace();
            long traceCursor = trace.eventCursor();
            trace.record("user_message", Map.of("text", normalizeText(message)));
            if (session.pendingApproval() != null) {
                return result(
                        new AgentTurn(PENDING_APPROVAL_REPLY, session.pendingApproval(), false, 0),
                        trace,
                        traceCursor);
            }

            List<ChatMessage> history = session.history();
            history.set(0, ChatMessage.system(systemPromptFactory.build()));
            history.add(ChatMessage.user(message));
            trimHistory(history);
            AgentTurn turn = agentLoop.run(history, session.guestContext(), trace);
            session.pendingApproval(turn.pendingApproval());
            trimHistory(history);
            return result(turn, trace, traceCursor);
        }
    }

    public ChatResult decide(ConciergeSession session, String approvalId, boolean approved) {
        Objects.requireNonNull(session, "session");
        synchronized (session) {
            PendingApproval pendingApproval = session.pendingApproval();
            if (pendingApproval == null || !Objects.equals(pendingApproval.approvalId(), approvalId)) {
                throw new ApprovalNotFoundException(approvalId);
            }

            SessionTrace trace = session.trace();
            long traceCursor = trace.eventCursor();
            Map<String, Object> decisionData = new LinkedHashMap<>();
            decisionData.put("approvalId", pendingApproval.approvalId());
            decisionData.put("tool", pendingApproval.toolName());
            decisionData.put("decision", approved ? "approved" : "rejected");
            trace.record("approval_decision", decisionData);
            session.pendingApproval(null);
            AgentTurn turn = agentLoop.resume(
                    session.history(),
                    session.guestContext(),
                    pendingApproval,
                    approved,
                    trace);
            session.pendingApproval(turn.pendingApproval());
            trimHistory(session.history());
            return result(turn, trace, traceCursor);
        }
    }

    private void trimHistory(List<ChatMessage> history) {
        int maxMessages = agentProperties.memory().maxMessages();
        while (history.size() > 1 && !"user".equals(history.get(1).role())) {
            history.remove(1);
        }
        while (history.size() - 1 > maxMessages) {
            int nextUser = -1;
            for (int index = 2; index < history.size(); index++) {
                if ("user".equals(history.get(index).role())) {
                    nextUser = index;
                    break;
                }
            }
            if (nextUser < 0) {
                break;
            }
            history.subList(1, nextUser).clear();
        }
    }

    private static ChatResult result(AgentTurn turn, SessionTrace trace, long traceCursor) {
        String normalizedReply = normalizeText(turn.reply());
        Map<String, Object> replyData = new LinkedHashMap<>();
        replyData.put("stepsUsed", turn.stepsUsed());
        replyData.put("stoppedByStepLimit", turn.stoppedByStepLimit());
        boolean awaitingApproval = turn.pendingApproval() != null;
        if (awaitingApproval) {
            replyData.put("awaitingApproval", true);
        } else {
            replyData.put("text", normalizedReply);
            replyData.put("awaitingApproval", false);
        }
        trace.record("final_reply", replyData);
        List<TraceEvent> requestTrace = trace.eventsSince(traceCursor);
        return new ChatResult(
                normalizedReply,
                turn.pendingApproval(),
                turn.stoppedByStepLimit(),
                turn.stepsUsed(),
                requestTrace);
    }

    private static String normalizeText(String reply) {
        if (reply == null) {
            return null;
        }
        return reply
                .replace('\u00A0', ' ')
                .replace('\u2007', ' ')
                .replace('\u202F', ' ')
                .replace('\u2010', '-')
                .replace('\u2011', '-');
    }
}
