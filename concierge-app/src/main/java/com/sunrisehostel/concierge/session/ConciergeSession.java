package com.sunrisehostel.concierge.session;

import java.util.ArrayList;
import java.util.List;

import com.sunrisehostel.concierge.agent.GuestContext;
import com.sunrisehostel.concierge.agent.PendingApproval;
import com.sunrisehostel.concierge.llm.ChatMessage;
import com.sunrisehostel.concierge.trace.SessionTrace;

public final class ConciergeSession {

    private final GuestContext guestContext;
    private final List<ChatMessage> history;
    private final SessionTrace trace;
    private volatile PendingApproval pendingApproval;

    ConciergeSession(GuestContext guestContext, String systemPrompt, SessionTrace trace) {
        this.guestContext = guestContext;
        this.history = new ArrayList<>(List.of(ChatMessage.system(systemPrompt)));
        this.trace = trace;
    }

    public GuestContext guestContext() {
        return guestContext;
    }

    public List<ChatMessage> history() {
        return history;
    }

    public SessionTrace trace() {
        return trace;
    }

    public PendingApproval pendingApproval() {
        return pendingApproval;
    }

    void pendingApproval(PendingApproval pendingApproval) {
        this.pendingApproval = pendingApproval;
    }
}
