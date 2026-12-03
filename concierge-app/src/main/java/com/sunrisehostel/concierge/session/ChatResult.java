package com.sunrisehostel.concierge.session;

import java.util.List;

import com.sunrisehostel.concierge.agent.PendingApproval;
import com.sunrisehostel.concierge.trace.TraceEvent;

public record ChatResult(
        String reply,
        PendingApproval pendingApproval,
        boolean stoppedByStepLimit,
        int stepsUsed,
        List<TraceEvent> trace) {

    public ChatResult {
        trace = List.copyOf(trace);
    }

    public ChatResult(String reply, PendingApproval pendingApproval, boolean stoppedByStepLimit, int stepsUsed) {
        this(reply, pendingApproval, stoppedByStepLimit, stepsUsed, List.of());
    }
}
