package com.sunrisehostel.concierge.session;

import com.sunrisehostel.concierge.agent.PendingApproval;

public record ChatResult(String reply, PendingApproval pendingApproval, boolean stoppedByStepLimit, int stepsUsed) {
}
