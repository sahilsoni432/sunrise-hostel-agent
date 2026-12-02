package com.sunrisehostel.concierge.session;

public class ApprovalNotFoundException extends RuntimeException {

    public ApprovalNotFoundException(String approvalId) {
        super("No pending approval found for id: " + approvalId);
    }
}
