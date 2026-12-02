package com.sunrisehostel.concierge.llm;

public class LlmException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String reason;

    public LlmException(int status, String reason) {
        super("LLM request failed (HTTP " + status + "): " + reason);
        this.status = status;
        this.reason = reason;
    }

    public int status() {
        return status;
    }

    public String reason() {
        return reason;
    }
}
