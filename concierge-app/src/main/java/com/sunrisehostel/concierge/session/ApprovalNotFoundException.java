package com.sunrisehostel.concierge.session;

public class ApprovalNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ApprovalNotFoundException(String approvalId) {
        super("No pending approval found for id: " + approvalId);
    }
}
