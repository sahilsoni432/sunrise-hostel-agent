package com.sunrisehostel.concierge.session;

import java.util.List;
import java.util.Objects;

import com.sunrisehostel.concierge.agent.AgentLoop;
import com.sunrisehostel.concierge.agent.AgentTurn;
import com.sunrisehostel.concierge.agent.PendingApproval;
import com.sunrisehostel.concierge.agent.SystemPromptFactory;
import com.sunrisehostel.concierge.config.AgentProperties;
import com.sunrisehostel.concierge.llm.ChatMessage;
import org.springframework.stereotype.Service;

@Service
public class ConciergeService {

    private static final String PENDING_APPROVAL_REPLY = "Please approve or reject the pending action first.";

    private final GuestDirectory guestDirectory;
    private final SystemPromptFactory systemPromptFactory;
    private final AgentLoop agentLoop;
    private final AgentProperties agentProperties;

    public ConciergeService(
            GuestDirectory guestDirectory,
            SystemPromptFactory systemPromptFactory,
            AgentLoop agentLoop,
            AgentProperties agentProperties) {
        this.guestDirectory = guestDirectory;
        this.systemPromptFactory = systemPromptFactory;
        this.agentLoop = agentLoop;
        this.agentProperties = agentProperties;
    }

    public ConciergeSession start(String guestId) {
        var guestContext = guestDirectory.contextFor(guestId)
                .orElseThrow(() -> new UnknownGuestException(guestId));
        return new ConciergeSession(guestContext, systemPromptFactory.build());
    }

    public ChatResult chat(ConciergeSession session, String message) {
        Objects.requireNonNull(session, "session");
        synchronized (session) {
            if (message == null || message.isBlank() || message.length() > agentProperties.maxMessageLength()) {
                throw new IllegalArgumentException(
                        "Please type a message of up to " + agentProperties.maxMessageLength() + " characters.");
            }
            if (session.pendingApproval() != null) {
                return new ChatResult(PENDING_APPROVAL_REPLY, session.pendingApproval(), false, 0);
            }

            List<ChatMessage> history = session.history();
            history.set(0, ChatMessage.system(systemPromptFactory.build()));
            history.add(ChatMessage.user(message));
            trimHistory(history);
            AgentTurn turn = agentLoop.run(history, session.guestContext());
            session.pendingApproval(turn.pendingApproval());
            trimHistory(history);
            return result(turn);
        }
    }

    public ChatResult decide(ConciergeSession session, String approvalId, boolean approved) {
        Objects.requireNonNull(session, "session");
        synchronized (session) {
            PendingApproval pendingApproval = session.pendingApproval();
            if (pendingApproval == null || !Objects.equals(pendingApproval.approvalId(), approvalId)) {
                throw new ApprovalNotFoundException(approvalId);
            }

            session.pendingApproval(null);
            AgentTurn turn = agentLoop.resume(
                    session.history(),
                    session.guestContext(),
                    pendingApproval,
                    approved);
            session.pendingApproval(turn.pendingApproval());
            trimHistory(session.history());
            return result(turn);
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

    private static ChatResult result(AgentTurn turn) {
        return new ChatResult(
                normalizeReply(turn.reply()),
                turn.pendingApproval(),
                turn.stoppedByStepLimit(),
                turn.stepsUsed());
    }

    private static String normalizeReply(String reply) {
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
