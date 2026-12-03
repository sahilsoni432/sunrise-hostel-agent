package com.sunrisehostel.concierge.session;

import java.util.ArrayList;
import java.util.List;

import com.sunrisehostel.concierge.agent.GuestContext;
import com.sunrisehostel.concierge.agent.PendingApproval;
import com.sunrisehostel.concierge.llm.ChatMessage;

public final class ConciergeSession {

    private final GuestContext guestContext;
    private final List<ChatMessage> history;
    private volatile PendingApproval pendingApproval;

    ConciergeSession(GuestContext guestContext, String systemPrompt) {
        this.guestContext = guestContext;
        this.history = new ArrayList<>(List.of(ChatMessage.system(systemPrompt)));
    }

    public GuestContext guestContext() {
        return guestContext;
    }

    public List<ChatMessage> history() {
        return history;
    }

    public PendingApproval pendingApproval() {
        return pendingApproval;
    }

    void pendingApproval(PendingApproval pendingApproval) {
        this.pendingApproval = pendingApproval;
    }
}
