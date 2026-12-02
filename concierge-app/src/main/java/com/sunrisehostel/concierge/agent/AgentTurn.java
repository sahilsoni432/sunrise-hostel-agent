package com.sunrisehostel.concierge.agent;

public record AgentTurn(String reply, PendingApproval pendingApproval, boolean stoppedByStepLimit, int stepsUsed) {
}
